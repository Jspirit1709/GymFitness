package com.fitnnes.gym.warmup

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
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

    private lateinit var previewView: PreviewView
    private lateinit var overlay: PoseOverlayView
    private lateinit var progress: ProgressBar
    private lateinit var tvCount: TextView
    private lateinit var tvTarget: TextView
    private lateinit var tvHint: TextView
    private lateinit var btnFlip: TextView
    private lateinit var btnEmergency: TextView

    private val counter = PushUpCounter()
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var detector: PoseDetector? = null
    private var provider: ProcessCameraProvider? = null
    private var target = 10
    private var useFront = true

    @Volatile
    private var finished = false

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

        target = AppPrefs.warmupReps
        useFront = AppPrefs.warmupFrontCamera
        progress.max = target
        progress.progress = 0
        tvCount.text = "0"
        tvTarget.text = getString(R.string.warmup_target, target)
        tvHint.setText(R.string.warmup_hint_start)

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

    private fun handlePose(pose: Pose, w: Int, h: Int, mirrored: Boolean) {
        if (finished) return
        overlay.setPose(pose, w, h, mirrored)

        val side = pickSide(pose)
        if (side == null) {
            counter.lostPosition()
            tvHint.setText(R.string.warmup_hint_visible)
            return
        }
        val horizontal = isBodyHorizontal(side)
        if (!horizontal) {
            counter.lostPosition()
            tvHint.setText(R.string.warmup_hint_position)
            return
        }

        tvHint.setText(R.string.warmup_hint_go)
        val counted = counter.update(elbowAngle(side), true, System.currentTimeMillis())
        if (counted) onRepCounted()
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
}
