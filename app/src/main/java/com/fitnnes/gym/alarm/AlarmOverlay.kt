package com.fitnnes.gym.alarm

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.fitnnes.gym.R
import com.fitnnes.gym.data.AppPrefs
import java.util.Locale

/**
 * La pantalla de alarma dibujada como ventana superpuesta (TYPE_APPLICATION_OVERLAY)
 * encima de cualquier app. Es lo que permite que la alarma "se abra sola" con el
 * celular desbloqueado y en uso (TikTok, YouTube, etc.), donde Android 10+ prohíbe
 * lanzar Activities desde segundo plano.
 *
 * Requiere el permiso "Mostrar sobre otras apps" (SYSTEM_ALERT_WINDOW). La
 * detección de movimiento sigue corriendo en AlarmService; aquí solo se muestra
 * el estado y el botón de mantener pulsado para apagarla.
 */
class AlarmOverlay(private val ctx: Context) {

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null

    private var holding = false
    private var holdStartMs = 0L
    private var previousListener: ((motionActive: Boolean, streak: Int, ringing: Boolean) -> Unit)? = null

    /** Muestra la ventana. Devuelve false si el permiso overlay no está dado. */
    fun show(): Boolean {
        if (view != null) return true
        val themed = ContextThemeWrapper(ctx, R.style.Theme_GymFitness)
        val v = LayoutInflater.from(themed).inflate(R.layout.activity_alarm, null)

        val tvClock = v.findViewById<TextView>(R.id.tvAlarmClock)
        val tvStreak = v.findViewById<TextView>(R.id.tvAlarmStreak)
        val tvMotionStatus = v.findViewById<TextView>(R.id.tvAlarmMotionStatus)
        val tvPrecommitment = v.findViewById<TextView>(R.id.tvAlarmPrecommitment)
        val holdButton = v.findViewById<FrameLayout>(R.id.holdButton)
        val holdProgress = v.findViewById<ProgressBar>(R.id.holdProgress)
        val tvHoldLabel = v.findViewById<TextView>(R.id.tvHoldLabel)

        // Sin preview de cámara en el overlay: CameraX necesita una LifecycleOwner
        // y la detección de movimiento ya corre en el AlarmService.
        v.findViewById<View>(R.id.alarmPreview)?.visibility = View.GONE

        tvClock.text = String.format(
            Locale.US, "%02d:%02d", AppPrefs.alarmHour, AppPrefs.alarmMinute
        )
        tvStreak.text = ctx.getString(R.string.alarm_streak, AppPrefs.alarmStreak)
        if (AppPrefs.alarmPrecommitment.isNotBlank()) {
            tvPrecommitment.text = AppPrefs.alarmPrecommitment
            tvPrecommitment.visibility = View.VISIBLE
        } else {
            tvPrecommitment.visibility = View.GONE
        }
        updateMotionHint(tvMotionStatus)

        tvHoldLabel.text = ctx.getString(R.string.alarm_hold_label, AppPrefs.alarmHoldSeconds)
        holdButton.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    holding = true
                    holdStartMs = SystemClock.elapsedRealtime()
                    tickHoldProgress(holdProgress)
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

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        )
        return try {
            wm.addView(v, lp)
            view = v

            // Estado en vivo desde el servicio: movimiento detectado, racha y cierre.
            // Se asigna después de addView para no dejar el listener del servicio
            // apuntando a una ventana que nunca se creó.
            previousListener = AlarmService.listener
            AlarmService.listener = { motionActive, streak, ringing ->
                handler.post {
                    if (!ringing) {
                        dismiss()
                        return@post
                    }
                    tvMotionStatus.text = ctx.getString(
                        if (motionActive) R.string.alarm_motion_found else R.string.alarm_motion_searching
                    )
                    tvStreak.text = ctx.getString(R.string.alarm_streak, streak)
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun updateMotionHint(tv: TextView) {
        val res = when {
            !AppPrefs.alarmMotionEnabled -> R.string.alarm_hold_only_hint
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED -> R.string.alarm_motion_hint
            else -> R.string.alarm_camera_denied_hint
        }
        tv.setText(res)
    }

    private fun tickHoldProgress(progress: ProgressBar) {
        if (!holding) return
        val holdMs = AppPrefs.alarmHoldSeconds * 1000L
        val elapsed = SystemClock.elapsedRealtime() - holdStartMs
        val pct = ((elapsed * 100) / holdMs).toInt().coerceIn(0, 100)
        progress.progress = pct
        if (pct >= 100) {
            holding = false
            // Mismo camino que el botón de AlarmActivity: el servicio marca la
            // alarma como cumplida, corta sonido/cámara y cierra esta ventana.
            ContextCompat.startForegroundService(ctx, AlarmService.dismissIntent(ctx))
            return
        }
        handler.postDelayed({ tickHoldProgress(progress) }, 50)
    }

    fun dismiss() {
        holding = false
        handler.removeCallbacksAndMessages(null)
        view?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        view = null
        AlarmService.listener = previousListener
        previousListener = null
    }
}
