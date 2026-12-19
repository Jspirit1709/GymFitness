package com.fitnnes.gym.alarm

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.fitnnes.gym.R
import com.fitnnes.gym.data.AppPrefs
import java.util.Locale

/**
 * Pantalla completa de la alarma. Se abre sola vía full-screen intent de la
 * notificación, por encima del lockscreen (showWhenLocked/turnScreenOn).
 *
 * Salidas:
 * - Automática: el AlarmService detecta movimiento sostenido y cierra esto.
 * - Manual: mantener pulsado el botón durante alarmHoldSeconds.
 * - Opcional: modo kiosco (startLockTask) si el usuario lo activó en ajustes.
 */
class AlarmActivity : AppCompatActivity() {

    private lateinit var tvClock: TextView
    private lateinit var tvStreak: TextView
    private lateinit var tvMotionStatus: TextView
    private lateinit var tvPrecommitment: TextView
    private lateinit var previewView: androidx.camera.view.PreviewView
    private lateinit var holdButton: FrameLayout
    private lateinit var holdProgress: ProgressBar
    private lateinit var tvHoldLabel: TextView

    private val holdHandler = Handler(Looper.getMainLooper())
    private var holding = false
    private var holdStartMs = 0L

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) bindCameraPreview()
            updateMotionHint()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pantalla completa sobre el bloqueo.
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )

        setContentView(R.layout.activity_alarm)

        // Esta pantalla solo se abre cuando la alarma suena: el AlarmReceiver
        // ya arrancó el servicio, pero si llegamos por la notificación
        // full-screen o por el startActivity del servicio puede que aún no
        // haya corrido onStartCommand. ensureRinging cubre ese hueco.
        if (!AlarmService.isRinging) {
            androidx.core.content.ContextCompat.startForegroundService(
                this, AlarmService.startIntent(this)
            )
        }
        // Rearma la siguiente ocurrencia ya: si el proceso muere después,
        // la alarma de mañana/semana que viene sigue programada.
        AlarmScheduler.schedule(this)

        // El botón atrás no sirve para escapar de la alarma: solo se apaga
        // con movimiento sostenido o manteniendo el botón.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { }
        })

        bindViews()
        setupHoldButton()

        tvClock.text = String.format(
            Locale.US, "%02d:%02d", AppPrefs.alarmHour, AppPrefs.alarmMinute
        )
        tvStreak.text = getString(R.string.alarm_streak, AppPrefs.alarmStreak)
        if (AppPrefs.alarmPrecommitment.isNotBlank()) {
            tvPrecommitment.text = AppPrefs.alarmPrecommitment
            tvPrecommitment.visibility = View.VISIBLE
        } else {
            tvPrecommitment.visibility = View.GONE
        }

        updateMotionHint()
        if (AppPrefs.alarmMotionEnabled) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED
            ) {
                bindCameraPreview()
            } else {
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        }

        // Modo kiosco: pide confirmación la primera vez (startLockTask sin
        // device owner muestra un diálogo del sistema; si se acepta, queda fijada).
        if (AppPrefs.alarmKiosk) {
            runCatching { startLockTask() }
                .onFailure { Log.w("AlarmActivity", "No se pudo fijar la pantalla", it) }
        }

        // Estado en vivo desde el servicio (movimiento detectado, racha, cierre).
        AlarmService.listener = { motionActive, streak, ringing ->
            runOnUiThread {
                if (!ringing) {
                    finish()
                    return@runOnUiThread
                }
                tvMotionStatus.text = getString(
                    if (motionActive) R.string.alarm_motion_found else R.string.alarm_motion_searching
                )
                tvMotionStatus.setTextColor(
                    ContextCompat.getColor(
                        this,
                        if (motionActive) R.color.green_check else R.color.text_secondary
                    )
                )
                tvStreak.text = getString(R.string.alarm_streak, streak)
            }
        }

        // Red de seguridad: si el servicio ya no está sonando cuando abrimos
        // (p. ej. se cumplió justo antes), cerramos la pantalla.
        holdHandler.postDelayed({
            if (!AlarmService.isRinging && !isFinishing) finish()
        }, 3000)
    }

    private fun bindViews() {
        tvClock = findViewById(R.id.tvAlarmClock)
        tvStreak = findViewById(R.id.tvAlarmStreak)
        tvMotionStatus = findViewById(R.id.tvAlarmMotionStatus)
        tvPrecommitment = findViewById(R.id.tvAlarmPrecommitment)
        previewView = findViewById(R.id.alarmPreview)
        holdButton = findViewById(R.id.holdButton)
        holdProgress = findViewById(R.id.holdProgress)
        tvHoldLabel = findViewById(R.id.tvHoldLabel)
    }

    private fun updateMotionHint() {
        val res = when {
            !AppPrefs.alarmMotionEnabled -> R.string.alarm_hold_only_hint
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED -> R.string.alarm_motion_hint
            else -> R.string.alarm_camera_denied_hint
        }
        tvMotionStatus.setText(res)
    }

    /** Preview de la cámara en la propia pantalla de alarma (espejo del análisis). */
    private fun bindCameraPreview() {
        try {
            val future = ProcessCameraProvider.getInstance(this)
            future.addListener({
                runCatching {
                    val provider = future.get()
                    val preview = Preview.Builder().build()
                    preview.setSurfaceProvider(previewView.surfaceProvider)
                    // Cámara frontal (el lado de la pantalla) para ver el rostro.
                    // scaleX negativo la deja en espejo, como un selfie.
                    val front = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                    previewView.scaleX = if (front) -1f else 1f
                    // No llamamos unbindAll(): eso soltaría también el ImageAnalysis
                    // que tiene el AlarmService. CameraX comparte la cámara entre
                    // ambos use cases sin problema.
                    provider.bindToLifecycle(
                        this,
                        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA,
                        preview
                    )
                }.onFailure { Log.w("AlarmActivity", "Preview de cámara no disponible", it) }
            }, ContextCompat.getMainExecutor(this))
        } catch (e: Exception) {
            Log.w("AlarmActivity", "CameraX no disponible", e)
        }
    }

    // ---------- Botón "mantener pulsado" ----------

    private fun setupHoldButton() {
        val holdMs = AppPrefs.alarmHoldSeconds * 1000L
        tvHoldLabel.text = getString(R.string.alarm_hold_label, AppPrefs.alarmHoldSeconds)

        holdButton.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    holding = true
                    holdStartMs = SystemClock.elapsedRealtime()
                    tickHoldProgress(holdMs)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    holding = false
                    holdProgress.progress = 0
                    true
                }
                else -> holding
            }
        }
    }

    private fun tickHoldProgress(holdMs: Long) {
        if (!holding) return
        val elapsed = SystemClock.elapsedRealtime() - holdStartMs
        val pct = ((elapsed * 100) / holdMs).toInt().coerceIn(0, 100)
        holdProgress.progress = pct
        if (pct >= 100) {
            holding = false
            dismissAlarm()
            return
        }
        holdHandler.postDelayed({ tickHoldProgress(holdMs) }, 50)
    }

    private fun dismissAlarm() {
        // El servicio marca la alarma como cumplida y se apaga; el listener
        // con ringing=false cerrará esta activity.
        androidx.core.content.ContextCompat.startForegroundService(
            this, AlarmService.dismissIntent(this)
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        holding = false
        AlarmService.listener = null
        if (AppPrefs.alarmKiosk) {
            runCatching { stopLockTask() }
        }
    }
}
