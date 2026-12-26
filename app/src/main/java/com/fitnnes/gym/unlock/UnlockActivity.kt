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
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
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
import com.fitnnes.gym.menu.MainActivity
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
 * Pantalla de desbloqueo que requiere 1 flexión correcta para pasar a la app principal.
 * Se configura como LAUNCHER para que se abra automáticamente al encender el dispositivo.
 */
class UnlockActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "UnlockActivity"
        private const val MIN_LIKELIHOOD = 0.5f
        private const val MAX_BODY_TILT_DEG = 40.0
        private const val REQUIRED_REPS = 1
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
    private var detector: PoseDetector? = null
    private var provider: ProcessCameraProvider? = null
    private var useFront = true

    private var elbowAngle = 0f
    private var phase = "idle" // idle, up, down
    private var reps = 0
    private var smoothedAngle: Float? = null

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                Toast.makeText(this, "Se necesita permiso de cámara para desbloquear", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_unlock)

        // Pantalla completa para parecer pantalla de desbloqueo
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        // Pedir dismiss del keyguard si la pantalla está bloqueada
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && km.isKeyguardLocked) {
            km.requestDismissKeyguard(this, null)
        }

        previewView = findViewById(R.id.unlockPreview)
        overlay = findViewById(R.id.unlockOverlay)
        tvStatus = findViewById(R.id.tvUnlockStatus)
        tvHint = findViewById(R.id.tvUnlockHint)

        tvStatus.text = "Haz 1 flexión para desbloquear"
        tvHint.text = "Colócate de lado a la cámara, cuerpo en línea recta"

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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Si ya estamos abiertos y recibimos un nuevo intent, pedir dismiss del keyguard
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && km.isKeyguardLocked) {
            km.requestDismissKeyguard(this, null)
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

    private fun elbowAngle(side: Side): Float {
        val ax = side.shoulder.position.x - side.elbow.position.x
        val ay = side.shoulder.position.y - side.elbow.position.y
        val bx = side.wrist.position.x - side.elbow.position.x
        val by = side.wrist.position.y - side.elbow.position.y
        val dot = ax * bx + ay * by
        val mag = sqrt(ax * ax + ay * ay) * sqrt(bx * bx + by * by)
        if (mag < 1e-3f) return 180f
        val cos = (dot / mag).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cos).toDouble()).toFloat()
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

    private fun handlePose(pose: Pose, w: Int, h: Int, mirrored: Boolean) {
        overlay.setPose(pose, w, h, mirrored, true, elbowAngle, PoseOverlayView.JointType.ELBOW, 0f, PoseOverlayView.ExerciseType.PUSHUP)

        val side = pickSide(pose)
        if (side == null) {
            phase = "idle"
            smoothedAngle = null
            tvHint.text = "Colócate de frente o de lado a la cámara"
            return
        }

        val horizontal = isPushupPosture(pose, side)
        if (!horizontal) {
            phase = "idle"
            smoothedAngle = null
            tvHint.text = "Cuerpo en línea recta"
            return
        }

        val angle = elbowAngle(side)
        smoothedAngle = smoothedAngle?.let { it + 0.5f * (angle - it) } ?: angle
        elbowAngle = smoothedAngle ?: angle

        when {
            elbowAngle >= 150f -> {
                if (phase == "down") {
                    reps++
                    if (reps >= REQUIRED_REPS) {
                        unlockApp()
                    } else {
                        tvStatus.text = "${REQUIRED_REPS - reps} más..."
                    }
                }
                phase = "up"
                tvHint.text = "Baja ahora"
            }
            elbowAngle <= 100f -> {
                if (phase == "up") phase = "down"
                tvHint.text = "Sube ahora"
            }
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

    private fun unlockApp() {
        tvStatus.text = "¡Desbloqueado!"
        handler.postDelayed({
            if (!intent.getBooleanExtra(EXTRA_FROM_PHONE_UNLOCK, false)) {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            finish()
        }, 500)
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
