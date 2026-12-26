package com.fitnnes.gym.unlock

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.fitnnes.gym.R
import com.fitnnes.gym.data.AppPrefs

/**
 * Ventana superpuesta (TYPE_APPLICATION_OVERLAY) que aparece automáticamente al desbloquear
 * el teléfono. No se puede cerrar con ningún botón hasta pulsar "Desbloquear" y completar
 * el ejercicio en UnlockActivity.
 */
class UnlockOverlay(private val ctx: Context) {

    companion object {
        private const val TAG = "UnlockOverlay"

        fun exerciseLabel(name: String, reps: Int): String {
            return when (name) {
                "SQUAT" -> if (reps == 1) "sentadilla" else "sentadillas"
                "SITUP" -> if (reps == 1) "abdominal" else "abdominales"
                "LUNGE" -> if (reps == 1) "zancada" else "zancadas"
                "JACK" -> if (reps == 1) "jumping jack" else "jumping jacks"
                else -> if (reps == 1) "flexión" else "flexiones"
            }
        }
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null

    val isShowing: Boolean
        get() = view != null

    fun show(): Boolean {
        if (view != null) return true
        if (!Settings.canDrawOverlays(ctx)) return false

        UnlockService.isUnlockPending = true

        val themed = ContextThemeWrapper(ctx, R.style.Theme_GymFitness)
        val v = LayoutInflater.from(themed).inflate(R.layout.overlay_unlock, null)

        val reps = AppPrefs.unlockReps
        val exName = AppPrefs.getTodayUnlockExerciseName()
        val label = exerciseLabel(exName, reps)
        v.findViewById<TextView>(R.id.tvOverlayUnlockDesc)?.text =
            "Haz $reps $label frente a la cámara para continuar"

        // Bloquear cualquier tecla (Atrás, Menú, etc.) para que no se cierre la superposición.
        v.isFocusableInTouchMode = true
        v.requestFocus()
        v.setOnKeyListener { _, _, _ -> true }

        v.findViewById<Button>(R.id.btnUnlockStart).setOnClickListener {
            dismiss()
            val intent = UnlockActivity.intent(ctx).apply {
                putExtra(UnlockActivity.EXTRA_FROM_PHONE_UNLOCK, true)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
            ctx.startActivity(intent)
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        return runCatching {
            wm.addView(v, params)
            view = v
            true
        }.onFailure {
            Log.e(TAG, "No se pudo mostrar UnlockOverlay", it)
        }.getOrDefault(false)
    }

    fun dismiss() {
        val v = view ?: return
        view = null
        handler.post {
            runCatching { wm.removeViewImmediate(v) }
        }
    }
}
