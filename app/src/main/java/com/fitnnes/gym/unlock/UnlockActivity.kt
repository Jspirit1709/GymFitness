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
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.menu.MainActivity
import com.fitnnes.gym.warmup.ExerciseCounter
import com.fitnnes.gym.warmup.PoseOverlayView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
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
        private const val MIN_LIKELIHOOD = 0.5f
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
    private var unlocked = false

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

        loadDailyExercise()

        val options = PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .build()
        detector = PoseDetection.getClient(options)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun loadDailyExercise() {
        val exName = AppPrefs.getTodayUnlockExerciseName()
        currentExercise = when (exName) {
            "SQUAT" -> ExerciseCounter.ExerciseType.SQUAT
            "SITUP" -> ExerciseCounter.ExerciseType.SITUP
            "LUNGE" -> ExerciseCounter.ExerciseType.LUNGE
            "JACK" -> ExerciseCounter.ExerciseType.JACK
            else -> ExerciseCounter.ExerciseType.PUSHUP
        }
        targetReps = AppPrefs.unlockReps
        useFront = AppPrefs.warmupFrontCamera
        val label = UnlockOverlay.exerciseLabel(exName, targetReps)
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

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!unlocked) {
            UnlockService.reassertUnlock(this)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!unlocked && !isChangingConfigurations) {
            UnlockService.reassertUnlock(this)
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
        val ax = a.position.x - b.position.x
        val ay = a.position.y - b.position.y
        val bx = c.position.x - b.position.x
        val by = c.position.y - b.position.y
        val dot = ax * bx + ay * by
        val mag = sqrt(ax * ax + ay * ay) * sqrt(bx * bx + by * by)
        if (mag < 1e-3f) return 180f
        val cos = (dot / mag).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cos).toDouble()).toFloat()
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

        val side = pickSide(pose)
        if (side == null) {
            counter.lostPosition()
            tvHint.text = "Colócate frente a la cámara"
            overlay.setPose(pose, w, h, mirrored, false, 0f, PoseOverlayView.JointType.ELBOW, 0f, PoseOverlayView.ExerciseType.PUSHUP)
            return
        }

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
                val label = UnlockOverlay.exerciseLabel(AppPrefs.getTodayUnlockExerciseName(), remaining)
                tvStatus.text = "Faltan $remaining $label..."
            }
        }
    }

    private fun unlockApp() {
        if (unlocked) return
        unlocked = true
        UnlockService.clearUnlockPending()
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
