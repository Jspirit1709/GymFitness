package com.fitnnes.gym.warmup

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.fitnnes.gym.R
import com.fitnnes.gym.alarm.MotionAnalyzer
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.menu.MainActivity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Calentamiento con cámara: detecta el esqueleto con ML Kit, dibuja las líneas y cuenta
 * flexiones. No se puede cerrar hasta llegar a la cantidad configurada (la única salida
 * extra es la de emergencia: mantener pulsado el texto de abajo 10 s).
 *
 * Es una Activity normal (no una ventana overlay) porque CameraX necesita un ciclo de
 * vida de Activity; por eso la cámara no funcionaba dentro de la superposición.
 */
class WarmupActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "WarmupActivity"
        const val NOTIFICATION_ID = 44
        private const val MIN_LIKELIHOOD = 0.5f
        private const val MAX_BODY_TILT_DEG = 40.0
        private const val EMERGENCY_HOLD_MS = 10_000L

        fun intent(context: Context): Intent = Intent(context, WarmupActivity::class.java)
    }

    enum class Difficulty {
        RELAXED,
        NORMAL,
        STRICT
    }

    private lateinit var previewView: PreviewView
    private lateinit var overlay: PoseOverlayView
    private lateinit var progress: ProgressBar
    private lateinit var tvCount: TextView
    private lateinit var tvTarget: TextView
    private lateinit var tvHint: TextView
    private lateinit var btnFlip: TextView
    private lateinit var btnEmergency: TextView
    private lateinit var spinnerDifficulty: Spinner
    private lateinit var btnPushup: TextView
    private lateinit var btnSquat: TextView
    private lateinit var btnSitup: TextView
    private lateinit var btnLunge: TextView
    private lateinit var btnJack: TextView
    private lateinit var btnPlank: TextView

    private val counter = ExerciseCounter()
    private var currentExercise = ExerciseCounter.ExerciseType.PUSHUP
    private var difficulty = Difficulty.NORMAL
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var detector: PoseDetector? = null
    private var provider: ProcessCameraProvider? = null
    private var target = 10
    private var useFront = true

    @Volatile
    private var finished = false

    @Volatile
    private var motionDetected = true
    private var motionAnalyzer: MotionAnalyzer? = null

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                Toast.makeText(this, R.string.warmup_no_camera, Toast.LENGTH_LONG).show()
                finish()
            }
        }

    private val emergencyExit = Runnable {
        finished = true
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_warmup)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)

        previewView = findViewById(R.id.warmupPreview)
        overlay = findViewById(R.id.warmupOverlay)
        progress = findViewById(R.id.warmupProgress)
        tvCount = findViewById(R.id.tvWarmupCount)
        tvTarget = findViewById(R.id.tvWarmupTarget)
        tvHint = findViewById(R.id.tvWarmupHint)
        btnFlip = findViewById(R.id.btnWarmupFlip)
        btnEmergency = findViewById(R.id.btnWarmupEmergency)
        spinnerDifficulty = findViewById(R.id.spinnerDifficulty)
        btnPushup = findViewById(R.id.btnPushup)
        btnSquat = findViewById(R.id.btnSquat)
        btnSitup = findViewById(R.id.btnSitup)
        btnLunge = findViewById(R.id.btnLunge)
        btnJack = findViewById(R.id.btnJack)
        btnPlank = findViewById(R.id.btnPlank)

        target = AppPrefs.warmupReps
        useFront = AppPrefs.warmupFrontCamera
        progress.max = target
        progress.progress = 0
        tvCount.text = "0"
        tvTarget.text = getString(R.string.warmup_target, target)
        tvHint.setText(R.string.warmup_hint_start)

        // Configurar spinner de dificultad
        val difficulties = arrayOf("Relajada", "Normal", "Estricta")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, difficulties)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerDifficulty.adapter = adapter
        spinnerDifficulty.setSelection(1) // Normal por defecto
        spinnerDifficulty.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>, view: View?, position: Int, id: Long) {
                difficulty = when (position) {
                    0 -> Difficulty.RELAXED
                    1 -> Difficulty.NORMAL
                    2 -> Difficulty.STRICT
                    else -> Difficulty.NORMAL
                }
                counter.reset()
                updateExerciseUI()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>) {}
        }

        // Configurar botones de ejercicios
        setupExerciseButtons()

        // Sin "atrás": solo se sale haciendo las flexiones.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                Toast.makeText(
                    this@WarmupActivity,
                    getString(R.string.warmup_locked, target - counter.count),
                    Toast.LENGTH_SHORT
                ).show()
            }
        })

        btnFlip.setOnClickListener {
            useFront = !useFront
            AppPrefs.warmupFrontCamera = useFront
            counter.lostPosition()
            overlay.setPose(null, 0, 0, useFront)
            bindCamera()
        }

        // Salida de emergencia: mantener pulsado 10 s (por si la cámara falla).
        btnEmergency.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> handler.postDelayed(emergencyExit, EMERGENCY_HOLD_MS)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handler.removeCallbacks(emergencyExit)
            }
            true
        }

        val options = com.google.mlkit.vision.pose.accurate.AccuratePoseDetectorOptions.Builder()
            .setDetectorMode(com.google.mlkit.vision.pose.accurate.AccuratePoseDetectorOptions.STREAM_MODE)
            .build()
        detector = PoseDetection.getClient(options)

        if (AppPrefs.warmupMotionEnabled) {
            motionAnalyzer = MotionAnalyzer { score ->
                motionDetected = score >= AppPrefs.warmupMotionThreshold
            }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            runCatching {
                provider = future.get()
                bindCamera()
            }.onFailure {
                Log.e(TAG, "No se pudo iniciar la cámara", it)
                tvHint.setText(R.string.warmup_camera_error)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {
        val p = provider ?: return
        val selector = when {
            useFront && p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
            p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
            else -> CameraSelector.DEFAULT_FRONT_CAMERA
        }
        val mirrored = selector == CameraSelector.DEFAULT_FRONT_CAMERA

        val preview = Preview.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }

        val analysis = ImageAnalysis.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_4_3)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        analysis.setAnalyzer(executor) { proxy ->
            val media = proxy.image
            val det = detector
            if (media == null || det == null || finished) {
                proxy.close()
                return@setAnalyzer
            }

            // Analizar movimiento si está activado
            motionAnalyzer?.analyze(proxy)

            val rotation = proxy.imageInfo.rotationDegrees
            val w = if (rotation % 180 == 0) proxy.width else proxy.height
            val h = if (rotation % 180 == 0) proxy.height else proxy.width
            val input = InputImage.fromMediaImage(media, rotation)
            det.process(input)
                .addOnSuccessListener { pose -> handlePose(pose, w, h, mirrored) }
                .addOnFailureListener { e -> Log.w(TAG, "Fallo de detección", e) }
                .addOnCompleteListener { proxy.close() }
        }

        runCatching {
            p.unbindAll()
            p.bindToLifecycle(this, selector, preview, analysis)
        }.onFailure {
            Log.e(TAG, "No se pudo enlazar la cámara", it)
            tvHint.setText(R.string.warmup_camera_error)
        }
    }

    // ---------- Detección y conteo ----------

    private class Side(
        val shoulder: PoseLandmark,
        val elbow: PoseLandmark,
        val wrist: PoseLandmark,
        val ref: PoseLandmark?
    ) {
        val score: Float
            get() = shoulder.inFrameLikelihood + elbow.inFrameLikelihood + wrist.inFrameLikelihood
    }

    private fun buildSide(pose: Pose, sh: Int, el: Int, wr: Int, hip: Int, knee: Int, ankle: Int): Side? {
        val s = pose.getPoseLandmark(sh) ?: return null
        val e = pose.getPoseLandmark(el) ?: return null
        val w = pose.getPoseLandmark(wr) ?: return null
        if (minOf(s.inFrameLikelihood, e.inFrameLikelihood, w.inFrameLikelihood) < MIN_LIKELIHOOD) return null
        val ref = listOf(hip, ankle, knee)
            .mapNotNull { pose.getPoseLandmark(it) }
            .firstOrNull { it.inFrameLikelihood >= MIN_LIKELIHOOD }
        return Side(s, e, w, ref)
    }

    private fun pickSide(pose: Pose): Side? {
        val left = buildSide(
            pose,
            PoseLandmark.LEFT_SHOULDER, PoseLandmark.LEFT_ELBOW, PoseLandmark.LEFT_WRIST,
            PoseLandmark.LEFT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.LEFT_ANKLE
        )
        val right = buildSide(
            pose,
            PoseLandmark.RIGHT_SHOULDER, PoseLandmark.RIGHT_ELBOW, PoseLandmark.RIGHT_WRIST,
            PoseLandmark.RIGHT_HIP, PoseLandmark.RIGHT_KNEE, PoseLandmark.RIGHT_ANKLE
        )
        return when {
            left == null -> right
            right == null -> left
            else -> if (left.score >= right.score) left else right
        }
    }

    private fun angle3Points(a: PoseLandmark, b: PoseLandmark, c: PoseLandmark): Float {
        // En 3D: el ángulo casi no cambia si te ve de frente, de lado o en diagonal.
        val p = a.position3D
        val q = b.position3D
        val r = c.position3D
        val ax = p.x - q.x; val ay = p.y - q.y; val az = p.z - q.z
        val bx = r.x - q.x; val by = r.y - q.y; val bz = r.z - q.z
        val mag = kotlin.math.sqrt(ax * ax + ay * ay + az * az) * kotlin.math.sqrt(bx * bx + by * by + bz * bz)
        if (mag < 1e-3f) return 180f
        val cos = ((ax * bx + ay * by + az * bz) / mag).coerceIn(-1f, 1f)
        return Math.toDegrees(kotlin.math.acos(cos).toDouble()).toFloat()
    }

    private fun elbowAngle(side: Side): Float {
        return angle3Points(side.shoulder, side.elbow, side.wrist)
    }

    private fun isBodyHorizontal(side: Side): Boolean {
        val ref = side.ref ?: return false
        val dx = abs(ref.position.x - side.shoulder.position.x)
        val dy = abs(ref.position.y - side.shoulder.position.y)
        if (dx + dy < 1f) return false
        val tilt = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        return tilt < MAX_BODY_TILT_DEG
    }

    /**
     * Acepta flexiones tanto de lado (cuerpo horizontal) como de frente (torso acortado
     * por perspectiva y muñecas a la altura o por debajo de los hombros).
     */
    private fun isPushupPosture(pose: Pose, side: Side): Boolean {
        if (isBodyHorizontal(side)) return true
        val ls = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER) ?: return false
        val rs = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER) ?: return false
        if (minOf(ls.inFrameLikelihood, rs.inFrameLikelihood) < MIN_LIKELIHOOD) return false
        val shoulderWidth = abs(ls.position.x - rs.position.x)
        if (shoulderWidth < 10f) return false

        val wristsOk = side.wrist.position.y >= side.shoulder.position.y - shoulderWidth * 0.35f
        if (!wristsOk) return false

        val hipType = if (side.shoulder.landmarkType == PoseLandmark.LEFT_SHOULDER) {
            PoseLandmark.LEFT_HIP
        } else {
            PoseLandmark.RIGHT_HIP
        }
        val hip = pose.getPoseLandmark(hipType)
        return if (hip != null && hip.inFrameLikelihood >= MIN_LIKELIHOOD) {
            abs(hip.position.y - side.shoulder.position.y) <= shoulderWidth * 1.65f
        } else {
            true
        }
    }

    private fun computeKneeAngle(pose: Pose, side: Side): Float {
        val isLeft = side.shoulder.landmarkType == PoseLandmark.LEFT_SHOULDER
        val pairs = if (isLeft) {
            listOf(
                Triple(PoseLandmark.LEFT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.LEFT_ANKLE),
                Triple(PoseLandmark.RIGHT_HIP, PoseLandmark.RIGHT_KNEE, PoseLandmark.RIGHT_ANKLE)
            )
        } else {
            listOf(
                Triple(PoseLandmark.RIGHT_HIP, PoseLandmark.RIGHT_KNEE, PoseLandmark.RIGHT_ANKLE),
                Triple(PoseLandmark.LEFT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.LEFT_ANKLE)
            )
        }

        for ((hId, kId, aId) in pairs) {
            val hip = pose.getPoseLandmark(hId) ?: continue
            val knee = pose.getPoseLandmark(kId) ?: continue
            val ankle = pose.getPoseLandmark(aId) ?: continue
            if (minOf(hip.inFrameLikelihood, knee.inFrameLikelihood, ankle.inFrameLikelihood) < MIN_LIKELIHOOD) {
                continue
            }
            val realAngle = angle3Points(hip, knee, ankle)
            // En vista frontal las rodillas apuntan hacia la cámara y el ángulo 2D se ve más abierto;
            // combinamos con la caída vertical de la cadera respecto a la pantorrilla.
            val shinLen = abs(ankle.position.y - knee.position.y)
            return if (shinLen > 10f) {
                val ratio = ((knee.position.y - hip.position.y) / shinLen).coerceIn(0f, 1.3f)
                val frontAngle = 80f + (ratio / 1.1f) * 95f
                minOf(realAngle, frontAngle)
            } else {
                realAngle
            }
        }
        return 180f
    }

    private fun computeTorsoAngle(pose: Pose, side: Side): Float {
        val isLeft = side.shoulder.landmarkType == PoseLandmark.LEFT_SHOULDER
        val hip = pose.getPoseLandmark(if (isLeft) PoseLandmark.LEFT_HIP else PoseLandmark.RIGHT_HIP)
        val knee = pose.getPoseLandmark(if (isLeft) PoseLandmark.LEFT_KNEE else PoseLandmark.RIGHT_KNEE)
        if (hip != null && knee != null &&
            minOf(hip.inFrameLikelihood, knee.inFrameLikelihood) >= MIN_LIKELIHOOD
        ) {
            return angle3Points(side.shoulder, hip, knee)
        }
        return if (isBodyHorizontal(side)) 0f else 90f
    }

    private fun handlePose(pose: Pose, w: Int, h: Int, mirrored: Boolean) {
        if (finished) return

        // Si la detección de movimiento está activada y no hay movimiento, no contar
        if (AppPrefs.warmupMotionEnabled && !motionDetected) {
            tvHint.setText(R.string.warmup_hint_visible)
            overlay.setPose(pose, w, h, mirrored, false, 0f, PoseOverlayView.JointType.ELBOW, 0f, PoseOverlayView.ExerciseType.PUSHUP)
            return
        }

        val side = pickSide(pose)
        if (side == null) {
            counter.lostPosition()
            tvHint.setText(R.string.warmup_hint_visible)
            overlay.setPose(pose, w, h, mirrored, false, 0f, PoseOverlayView.JointType.ELBOW, 0f, PoseOverlayView.ExerciseType.PUSHUP)
            return
        }

        val elbowAngle = elbowAngle(side)
        val kneeAngle = computeKneeAngle(pose, side)
        val torsoAngle = computeTorsoAngle(pose, side)
        val spread = calculateSpread(pose)
        val horizontal = isPushupPosture(pose, side)

        // Determinar validez según ejercicio y dificultad
        val isValid = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> horizontal && elbowAngle >= getDifficultyThreshold("pushTop")
            ExerciseCounter.ExerciseType.SQUAT -> kneeAngle >= getDifficultyThreshold("sqUp")
            ExerciseCounter.ExerciseType.SITUP -> torsoAngle >= getDifficultyThreshold("sitUp")
            ExerciseCounter.ExerciseType.LUNGE -> kneeAngle >= getDifficultyThreshold("lgUp") && spread > 0.5f && spread < 2.6f
            ExerciseCounter.ExerciseType.JACK -> spread < getDifficultyThreshold("jackClose") && spread > 0.1f
            ExerciseCounter.ExerciseType.PLANK -> torsoAngle < 45f && kneeAngle >= 155f
        }

        val counted = counter.update(
            currentExercise,
            elbowAngle,
            kneeAngle,
            torsoAngle,
            spread,
            horizontal,
            System.currentTimeMillis()
        )

        // Calcular gauge de profundidad
        val gauge = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> 1f - (elbowAngle / getDifficultyThreshold("pushTop"))
            ExerciseCounter.ExerciseType.SQUAT -> 1f - (kneeAngle / getDifficultyThreshold("sqUp"))
            ExerciseCounter.ExerciseType.SITUP -> 1f - (torsoAngle / getDifficultyThreshold("sitUp"))
            ExerciseCounter.ExerciseType.LUNGE -> 1f - (kneeAngle / getDifficultyThreshold("lgUp"))
            ExerciseCounter.ExerciseType.JACK -> minOf(spread / 2f, 1f)
            ExerciseCounter.ExerciseType.PLANK -> maxOf(0f, 1f - (torsoAngle / 45f))
        }

        val jointType = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> PoseOverlayView.JointType.ELBOW
            ExerciseCounter.ExerciseType.SQUAT -> PoseOverlayView.JointType.KNEE
            ExerciseCounter.ExerciseType.SITUP -> PoseOverlayView.JointType.HIP
            ExerciseCounter.ExerciseType.LUNGE -> PoseOverlayView.JointType.KNEE
            ExerciseCounter.ExerciseType.JACK -> PoseOverlayView.JointType.KNEE
            ExerciseCounter.ExerciseType.PLANK -> PoseOverlayView.JointType.HIP
        }

        overlay.setPose(
            pose, w, h, mirrored,
            isValid,
            when (jointType) {
                PoseOverlayView.JointType.ELBOW -> counter.currentElbow
                PoseOverlayView.JointType.KNEE -> counter.currentKnee
                PoseOverlayView.JointType.HIP -> counter.currentTorso
            },
            jointType,
            gauge.coerceIn(0f, 1f),
            when (currentExercise) {
                ExerciseCounter.ExerciseType.PUSHUP -> PoseOverlayView.ExerciseType.PUSHUP
                ExerciseCounter.ExerciseType.SQUAT -> PoseOverlayView.ExerciseType.SQUAT
                ExerciseCounter.ExerciseType.SITUP -> PoseOverlayView.ExerciseType.SITUP
                ExerciseCounter.ExerciseType.LUNGE -> PoseOverlayView.ExerciseType.LUNGE
                ExerciseCounter.ExerciseType.JACK -> PoseOverlayView.ExerciseType.JACK
                ExerciseCounter.ExerciseType.PLANK -> PoseOverlayView.ExerciseType.PLANK
            }
        )

        if (!isValid) {
            tvHint.setText(getValidationMessage())
        } else {
            tvHint.setText(R.string.warmup_hint_go)
        }

        if (counted) onRepCounted()
    }

    private fun calculateSpread(pose: Pose): Float {
        val leftAnkle = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE) ?: return 0f
        val rightAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE) ?: return 0f
        val leftShoulder = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER) ?: return 0f
        val rightShoulder = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER) ?: return 0f
        
        val shoulderWidth = Math.abs(leftShoulder.position.x - rightShoulder.position.x)
        if (shoulderWidth < 1f) return 0f
        return Math.abs(leftAnkle.position.x - rightAnkle.position.x) / shoulderWidth
    }

    private fun getDifficultyThreshold(key: String): Float {
        return when (difficulty) {
            Difficulty.RELAXED -> when (key) {
                "pushTop" -> 140f
                "pushDepth" -> 110f
                "sqUp" -> 148f
                "sqDown" -> 118f
                "sitUp" -> 138f
                "lgUp" -> 158f
                "lgDown" -> 112f
                "jackClose" -> 1.1f
                "jackWide" -> 1.45f
                else -> 150f
            }
            Difficulty.NORMAL -> when (key) {
                "pushTop" -> 160f
                "pushDepth" -> 95f
                "sqUp" -> 160f
                "sqDown" -> 100f
                "sitUp" -> 150f
                "lgUp" -> 165f
                "lgDown" -> 100f
                "jackClose" -> 0.9f
                "jackWide" -> 1.7f
                else -> 150f
            }
            Difficulty.STRICT -> when (key) {
                "pushTop" -> 170f
                "pushDepth" -> 80f
                "sqUp" -> 168f
                "sqDown" -> 90f
                "sitUp" -> 158f
                "lgUp" -> 170f
                "lgDown" -> 90f
                "jackClose" -> 0.78f
                "jackWide" -> 1.95f
                else -> 170f
            }
        }
    }

    private fun getValidationMessage(): Int {
        return when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> R.string.warmup_hint_position
            ExerciseCounter.ExerciseType.SQUAT -> R.string.warmup_hint_position
            ExerciseCounter.ExerciseType.SITUP -> R.string.warmup_hint_position
            ExerciseCounter.ExerciseType.LUNGE -> R.string.warmup_hint_position
            ExerciseCounter.ExerciseType.JACK -> R.string.warmup_hint_position
            ExerciseCounter.ExerciseType.PLANK -> R.string.warmup_hint_position
        }
    }

    private fun onRepCounted() {
        val n = counter.count
        tvCount.text = n.toString()
        progress.progress = n.coerceAtMost(target)
        tvCount.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (n >= target) completeWarmup()
    }

    private fun completeWarmup() {
        if (finished) return
        finished = true
        tvHint.setText(R.string.warmup_done)
        handler.postDelayed({
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_WORKOUTS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
        }, 1200L)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { provider?.unbindAll() }
        runCatching { detector?.close() }
        detector = null
        executor.shutdown()
        super.onDestroy()
    }

    private fun setupExerciseButtons() {
        val exerciseButtons = mapOf(
            btnPushup to ExerciseCounter.ExerciseType.PUSHUP,
            btnSquat to ExerciseCounter.ExerciseType.SQUAT,
            btnSitup to ExerciseCounter.ExerciseType.SITUP,
            btnLunge to ExerciseCounter.ExerciseType.LUNGE,
            btnJack to ExerciseCounter.ExerciseType.JACK,
            btnPlank to ExerciseCounter.ExerciseType.PLANK
        )

        for ((btn, exercise) in exerciseButtons) {
            btn.setOnClickListener {
                currentExercise = exercise
                counter.reset()
                tvCount.text = "0"
                progress.progress = 0
                updateExerciseUI()
            }
        }

        updateExerciseUI()
    }

    private fun updateExerciseUI() {
        val exerciseNames = mapOf(
            ExerciseCounter.ExerciseType.PUSHUP to "Flexiones",
            ExerciseCounter.ExerciseType.SQUAT to "Sentadillas",
            ExerciseCounter.ExerciseType.SITUP to "Abdominales",
            ExerciseCounter.ExerciseType.LUNGE to "Zancadas",
            ExerciseCounter.ExerciseType.JACK to "Jumping Jacks",
            ExerciseCounter.ExerciseType.PLANK to "Plancha"
        )

        val exerciseHints = mapOf(
            ExerciseCounter.ExerciseType.PUSHUP to "De lado a la cámara, cuerpo en línea recta.",
            ExerciseCounter.ExerciseType.SQUAT to "De frente, pies a la anchura de los hombros.",
            ExerciseCounter.ExerciseType.SITUP to "De lado, tumbado, rodillas dobladas.",
            ExerciseCounter.ExerciseType.LUNGE to "De lado, paso largo, tronco recto.",
            ExerciseCounter.ExerciseType.JACK to "De frente y de cuerpo entero, con sitio.",
            ExerciseCounter.ExerciseType.PLANK to "De lado. Aquí se cuenta tiempo, no reps."
        )

        tvTarget.text = when (currentExercise) {
            ExerciseCounter.ExerciseType.PLANK -> "Tiempo"
            else -> getString(R.string.warmup_target, target)
        }
        tvHint.text = exerciseHints[currentExercise] ?: ""

        // Actualizar estado visual de botones
        val buttons = listOf(btnPushup, btnSquat, btnSitup, btnLunge, btnJack, btnPlank)
        val selectedBtn = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> btnPushup
            ExerciseCounter.ExerciseType.SQUAT -> btnSquat
            ExerciseCounter.ExerciseType.SITUP -> btnSitup
            ExerciseCounter.ExerciseType.LUNGE -> btnLunge
            ExerciseCounter.ExerciseType.JACK -> btnJack
            ExerciseCounter.ExerciseType.PLANK -> btnPlank
        }

        for (btn in buttons) {
            if (btn == selectedBtn) {
                btn.background.setTint(Color.parseColor("#46ff8a"))
                btn.setTextColor(Color.parseColor("#04170c"))
            } else {
                btn.background.setTint(Color.parseColor("#121a15"))
                btn.setTextColor(Color.parseColor("#e6f5ea"))
            }
        }
    }
}
