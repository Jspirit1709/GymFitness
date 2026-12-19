package com.fitnnes.gym.camera

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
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

    fun attach(activity: AppCompatActivity, view: PreviewView) {
        if (!AppPrefs.cornerCameraEnabled ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            view.visibility = android.view.View.GONE
            return
        }
        view.visibility = android.view.View.VISIBLE
        try {
            val future = ProcessCameraProvider.getInstance(activity)
            future.addListener({
                runCatching {
                    val p = future.get()
                    provider = p
                    val prev = Preview.Builder().build()
                    prev.setSurfaceProvider(view.surfaceProvider)
                    // Desvincula el preview anterior (si venía de otra pantalla)
                    // antes de atar este a el ciclo de vida de la activity.
                    preview?.let { p.unbind(it) }
                    preview = prev
                    val front = p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                    view.scaleX = if (front) -1f else 1f
                    p.bindToLifecycle(
                        activity,
                        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA,
                        prev
                    )
                }.onFailure { Log.w(TAG, "No se pudo abrir la cámara", it) }
            }, ContextCompat.getMainExecutor(activity))
        } catch (e: Exception) {
            Log.w(TAG, "CameraX no disponible", e)
        }
    }

    fun detach() {
        runCatching {
            preview?.let { provider?.unbind(it) }
        }
    }
}
