package com.fitnnes.gym.unlock

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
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
import com.fitnnes.gym.warmup.ExerciseCounter
import com.fitnnes.gym.warmup.PoseOverlayView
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
 * Pantalla de desbloqueo con cámara: no se puede cerrar con ningún botón hasta completar
 * el ejercicio configurado para el día (predeterminado: 1 flexión) y al terminar redirige
 * a la pestaña de Entrenamientos.
 */
class UnlockActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "UnlockActivity"
        private const val MIN_LIKELIHOOD = 0.6f
        private const val MAX_BODY_TILT_DEG = 40.0
        const val EXTRA_FROM_PHONE_UNLOCK = "com.fitnnes.gym.FROM_PHONE_UNLOCK"

        @Volatile
        var isActive = false
            private set

        fun intent(context: Context): Intent = Intent(context, UnlockActivity::class.java)
    }

    private lateinit var previewView: PreviewView
    private lateinit var overlay: PoseOverlayView
    private lateinit var tvStatus: TextView
    private lateinit var tvHint: TextView

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val counter = ExerciseCounter()
    private var detector: PoseDetector? = null
    private var provider: ProcessCameraProvider? = null
    private var useFront = true

    private var currentExercise = ExerciseCounter.ExerciseType.PUSHUP
    private var targetReps = 1
    private var exerciseName = "PUSHUP"
    private var unlocked = false
    private var windowKey = ""

    @Volatile
    private var motionDetected = true
    private var motionAnalyzer: MotionAnalyzer? = null

    // Mantener 15 s da la prueba por cumplida; el horario sigue activo.
    private val skip = Runnable { unlockApp() }
    // Llena la barra mientras se mantiene presionado (150 pasos de 100 ms).
    private val fill = object : Runnable {
        override fun run() {
            findViewById<android.widget.ProgressBar>(R.id.pbUnlockEmergency).incrementProgressBy(1)
            handler.postDelayed(this, 100L)
        }
    }
    private fun showFill(on: Boolean) {
        val bar = findViewById<android.widget.ProgressBar>(R.id.pbUnlockEmergency)
        handler.removeCallbacks(fill)
        bar.progress = 0
        bar.visibility = if (on) View.VISIBLE else View.INVISIBLE
        if (on) handler.postDelayed(fill, 100L)
    }

    private val windowCheck = object : Runnable {
        override fun run() {
            if (UnlockSchedule.current() == null) finish() else handler.postDelayed(this, 1000L)
        }
    }

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                Toast.makeText(this, "Se necesita permiso de cámara para desbloquear", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_unlock)

        // Bloquear botón Atrás para que no se cierre hasta terminar el ejercicio.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // No hacer nada: no se puede cerrar hasta completar el ejercicio.
            }
        })

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && km.isKeyguardLocked) {
            km.requestDismissKeyguard(this, null)
        }

        previewView = findViewById(R.id.unlockPreview)
        overlay = findViewById(R.id.unlockOverlay)
        tvStatus = findViewById(R.id.tvUnlockStatus)
        tvHint = findViewById(R.id.tvUnlockHint)

        val window = UnlockSchedule.current()
        if (window == null) {
            finish()
            return
        }
        windowKey = window.key
        loadDailyExercise(window.day)
        handler.post(windowCheck)

        findViewById<View>(R.id.btnUnlockEmergency).visibility =
            if (AppPrefs.unlockEmergencyEnabled) View.VISIBLE else View.GONE

        // Salida de emergencia: mantener 20 segundos (por si falla la cámara).
        findViewById<View>(R.id.btnUnlockEmergency).setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    handler.postDelayed(skip, 15_000L)
                    showFill(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(skip)
                    showFill(false)
                }
            }
            true
        }

        val options = com.google.mlkit.vision.pose.accurate.AccuratePoseDetectorOptions.Builder()
            .setDetectorMode(com.google.mlkit.vision.pose.accurate.AccuratePoseDetectorOptions.STREAM_MODE)
            .build()
        detector = PoseDetection.getClient(options)

        if (AppPrefs.unlockMotionEnabled) {
            motionAnalyzer = MotionAnalyzer { score ->
                motionDetected = score >= AppPrefs.unlockMotionThreshold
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

    private fun loadDailyExercise(day: Int) {
        val exName = AppPrefs.getUnlockExerciseForDay(day)
        exerciseName = exName
        currentExercise = when (exName) {
            "SQUAT" -> ExerciseCounter.ExerciseType.SQUAT
            "SITUP" -> ExerciseCounter.ExerciseType.SITUP
            "LUNGE" -> ExerciseCounter.ExerciseType.LUNGE
            "JACK" -> ExerciseCounter.ExerciseType.JACK
            else -> ExerciseCounter.ExerciseType.PUSHUP
        }
        targetReps = AppPrefs.getUnlockReps(day)
        val label = UnlockSchedule.exerciseLabel(exName, targetReps)
        tvStatus.text = "Haz $targetReps $label para desbloquear"
        tvHint.text = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> "Colócate de frente o de lado a la cámara"
            ExerciseCounter.ExerciseType.SQUAT -> "De frente o de lado, pies a la anchura de los hombros"
            ExerciseCounter.ExerciseType.SITUP -> "De lado, tumbado, rodillas dobladas"
            ExerciseCounter.ExerciseType.LUNGE -> "De frente o de lado, paso largo"
            ExerciseCounter.ExerciseType.JACK -> "De frente y de cuerpo entero"
            ExerciseCounter.ExerciseType.PLANK -> "De frente o de lado"
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && km.isKeyguardLocked) {
            km.requestDismissKeyguard(this, null)
        }
    }

    override fun onResume() {
        super.onResume()
        isActive = true
    }

    override fun onPause() {
        isActive = false
        super.onPause()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            runCatching {
                provider = future.get()
                bindCamera()
            }.onFailure {
                Log.e(TAG, "No se pudo iniciar la cámara", it)
                tvHint.text = "Error de cámara"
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
            if (media == null || det == null) {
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
            tvHint.text = "Error de cámara"
        }
    }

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
        // Descarta "brazos" diminutos detectados sobre la cara o el fondo.
        if (kotlin.math.hypot(s.position.x - e.position.x, s.position.y - e.position.y) < 40f) return null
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
            val shinLen = abs(ankle.position.y - knee.position.y)
            return if (shinLen > 10f && realAngle > 180f) {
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

    private fun calculateSpread(pose: Pose): Float {
        val leftAnkle = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE) ?: return 0f
        val rightAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE) ?: return 0f
        val leftShoulder = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER) ?: return 0f
        val rightShoulder = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER) ?: return 0f
        val shoulderWidth = abs(leftShoulder.position.x - rightShoulder.position.x)
        if (shoulderWidth < 1f) return 0f
        return abs(leftAnkle.position.x - rightAnkle.position.x) / shoulderWidth
    }

    private fun handlePose(pose: Pose, w: Int, h: Int, mirrored: Boolean) {
        if (unlocked) return

        // Si la detección de movimiento está activada y no hay movimiento, no contar
        if (AppPrefs.unlockMotionEnabled && !motionDetected) {
            overlay.visibility = View.INVISIBLE
            tvHint.text = "Mueve el cuerpo para contar"
            return
        }

        val side = pickSide(pose)
        if (side == null) {
            counter.lostPosition()
            overlay.visibility = View.INVISIBLE
            tvHint.text = "Con buena luz, que se vean hombros, codos y manos"
            return
        }
        overlay.visibility = View.VISIBLE

        val elbowAngle = elbowAngle(side)
        val kneeAngle = computeKneeAngle(pose, side)
        val torsoAngle = computeTorsoAngle(pose, side)
        val spread = calculateSpread(pose)
        val horizontal = isPushupPosture(pose, side)

        val isValid = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> horizontal
            ExerciseCounter.ExerciseType.SQUAT -> kneeAngle >= 100f || kneeAngle < 100f
            ExerciseCounter.ExerciseType.SITUP -> torsoAngle >= 90f || torsoAngle < 150f
            ExerciseCounter.ExerciseType.LUNGE -> spread > 0.2f
            ExerciseCounter.ExerciseType.JACK -> true
            ExerciseCounter.ExerciseType.PLANK -> true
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

        val jointType = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> PoseOverlayView.JointType.ELBOW
            ExerciseCounter.ExerciseType.SQUAT,
            ExerciseCounter.ExerciseType.LUNGE,
            ExerciseCounter.ExerciseType.JACK -> PoseOverlayView.JointType.KNEE
            ExerciseCounter.ExerciseType.SITUP,
            ExerciseCounter.ExerciseType.PLANK -> PoseOverlayView.JointType.HIP
        }

        val displayAngle = when (jointType) {
            PoseOverlayView.JointType.ELBOW -> counter.currentElbow
            PoseOverlayView.JointType.KNEE -> counter.currentKnee
            PoseOverlayView.JointType.HIP -> counter.currentTorso
        }

        val gauge = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> 1f - (elbowAngle / 160f)
            ExerciseCounter.ExerciseType.SQUAT -> 1f - (kneeAngle / 160f)
            ExerciseCounter.ExerciseType.SITUP -> 1f - (torsoAngle / 150f)
            ExerciseCounter.ExerciseType.LUNGE -> 1f - (kneeAngle / 165f)
            ExerciseCounter.ExerciseType.JACK -> minOf(spread / 2f, 1f)
            ExerciseCounter.ExerciseType.PLANK -> 1f
        }.coerceIn(0f, 1f)

        val overlayEx = when (currentExercise) {
            ExerciseCounter.ExerciseType.PUSHUP -> PoseOverlayView.ExerciseType.PUSHUP
            ExerciseCounter.ExerciseType.SQUAT -> PoseOverlayView.ExerciseType.SQUAT
            ExerciseCounter.ExerciseType.SITUP -> PoseOverlayView.ExerciseType.SITUP
            ExerciseCounter.ExerciseType.LUNGE -> PoseOverlayView.ExerciseType.LUNGE
            ExerciseCounter.ExerciseType.JACK -> PoseOverlayView.ExerciseType.JACK
            ExerciseCounter.ExerciseType.PLANK -> PoseOverlayView.ExerciseType.PLANK
        }

        overlay.setPose(pose, w, h, mirrored, isValid, displayAngle, jointType, gauge, overlayEx)

        if (currentExercise == ExerciseCounter.ExerciseType.PUSHUP && !horizontal) {
            tvHint.text = "Colócate en posición de flexión (de frente o de lado)"
        } else if (counter.phase == ExerciseCounter.Phase.DOWN) {
            tvHint.text = "¡Sube ahora!"
        } else {
            tvHint.text = "Baja para completar"
        }

        if (counted) {
            tvStatus.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val remaining = targetReps - counter.count
            if (remaining <= 0) {
                unlockApp()
            } else {
                val label = UnlockSchedule.exerciseLabel(exerciseName, remaining)
                tvStatus.text = "Faltan $remaining $label..."
            }
        }
    }

    private fun unlockApp() {
        if (unlocked) return
        unlocked = true
        AppPrefs.unlockDoneKey = windowKey
        tvStatus.text = "¡Desbloqueado!"
        handler.postDelayed({
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_WORKOUTS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            finish()
        }, 450)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { provider?.unbindAll() }
        runCatching { detector?.close() }
        detector = null
        executor.shutdown()
        super.onDestroy()
    }
}
