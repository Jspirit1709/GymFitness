package com.fitnnes.gym.unlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * BroadcastReceiver que recibe las alarmas de desbloqueo por día.
 * Asegura que el UnlockService esté corriendo para mostrar el overlay.
 */
class UnlockReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "UnlockReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "UnlockReceiver: ${intent.action}")

        if (intent.action == UnlockScheduler.ACTION_START_WINDOW) {
            // Asegurar que el servicio esté corriendo
            if (!UnlockService.isRunning) {
                ContextCompat.startForegroundService(context, UnlockService.startIntent(context))
            }
        }
    }
}
