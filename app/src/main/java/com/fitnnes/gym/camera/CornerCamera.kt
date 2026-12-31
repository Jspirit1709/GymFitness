package com.fitnnes.gym.camera

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import android.os.SystemClock
import com.fitnnes.gym.warmup.PoseOverlayView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.accurate.AccuratePoseDetectorOptions
import java.util.concurrent.Executors
import kotlin.math.hypot
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.fitnnes.gym.data.AppPrefs

/**
 * Mini preview de cámara en la esquina de la app. Se usa como "prueba de
 * vida": mientras la app está abierta se ve que estás delante del móvil.
 *
 * Uso: attach() en onResume, detach() en onPause. Solo una pantalla puede
 * tenerla activa a la vez (MainActivity o TimerActivity).
 */
object CornerCamera {

    private const val TAG = "CornerCamera"
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var overlay: PoseOverlayView? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val detector by lazy {
        PoseDetection.getClient(
            AccuratePoseDetectorOptions.Builder()
                .setDetectorMode(AccuratePoseDetectorOptions.STREAM_MODE)
                .build()
        )
    }
    private var points = emptyMap<Int, Pair<Float, Float>>()
    private var lastMove = 0L
    private var lastFrame = 0L

    fun attach(activity: AppCompatActivity, view: PreviewView) {
        if (!AppPrefs.cornerCameraEnabled ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            view.visibility = android.view.View.GONE
            return
        }
        view.visibility = android.view.View.VISIBLE
        view.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        lastMove = SystemClock.elapsedRealtime()
        lastFrame = 0L
        points = emptyMap()
        try {
            val future = ProcessCameraProvider.getInstance(activity)
            future.addListener({
                runCatching {
                    val p = future.get()
                    provider = p
                    p.unbindAll()
                    val prev = Preview.Builder().build()
                    prev.setSurfaceProvider(view.surfaceProvider)
                    preview = prev
                    overlay?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
                    val lines = PoseOverlayView(activity)
                    overlay = lines
                    val frames = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    frames.setAnalyzer(executor) { proxy ->
                        val media = proxy.image
                        if (media == null) {
                            proxy.close()
                            return@setAnalyzer
                        }
                        val rotation = proxy.imageInfo.rotationDegrees
                        val w = if (rotation % 180 == 0) proxy.width else proxy.height
                        val h = if (rotation % 180 == 0) proxy.height else proxy.width
                        detector.process(InputImage.fromMediaImage(media, rotation))
                            .addOnSuccessListener { pose ->
                                lines.setPose(pose, w, h, lines.tag == true)
                                track(pose, w)
                            }
                            .addOnCompleteListener { proxy.close() }
                    }
                    analysis = frames
                    val front = p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                    view.scaleX = 1f
                    lines.tag = front
                    p.bindToLifecycle(
                        activity,
                        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA,
                        prev,
                        frames
                    )
                    val parent = view.parent as? android.view.ViewGroup
                    if (parent != null) {
                        val lp = android.widget.FrameLayout.LayoutParams(view.layoutParams as android.widget.FrameLayout.LayoutParams)
                        parent.addView(lines, lp)
                        lines.bringToFront()
                    } else {
                        view.addView(lines, android.widget.FrameLayout.LayoutParams(-1, -1))
                    }
                }.onFailure { Log.w(TAG, "No se pudo abrir la cámara", it) }
            }, ContextCompat.getMainExecutor(activity))
        } catch (e: Exception) {
            Log.w(TAG, "CameraX no disponible", e)
        }
    }

    /** Sin movimiento durante el tiempo de espera, el reloj "Hoy" deja de avanzar. */
    private fun track(pose: Pose, width: Int) {
        val now = SystemClock.elapsedRealtime()
        val current = pose.allPoseLandmarks
            .filter { it.inFrameLikelihood >= 0.6f }
            .associate { it.landmarkType to (it.position.x to it.position.y) }
        val moves = current.mapNotNull { (type, p) ->
            points[type]?.let { hypot(p.first - it.first, p.second - it.second) }
        }
        // Se mueve si el desplazamiento medio supera el 1.5 % del ancho.
        if (moves.size >= 3 && moves.average() > width * 0.015) lastMove = now
        points = current
        lastFrame = now
    }

    /** true si la cámara lleva más del tiempo de espera sin verte mover. */
    val idle: Boolean
        get() = AppPrefs.motionPause && lastFrame > 0L &&
            SystemClock.elapsedRealtime() - lastMove > AppPrefs.motionWaitSeconds * 1000L

    fun detach() {
        lastFrame = 0L
        lastMove = 0L
        points = emptyMap()
        overlay?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        overlay = null
        runCatching { provider?.unbindAll() }
    }
}
