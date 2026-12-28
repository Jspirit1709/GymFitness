package com.fitnnes.gym.unlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.fitnnes.gym.alarm.AlarmScheduler

/**
 * BroadcastReceiver que:
 * 1. Inicia el servicio de primer plano (mediaPlayback) al encender el dispositivo
 * 2. Lanza la pantalla de desbloqueo cuando el usuario desbloquea
 * 3. Reprograma las alarmas después de reiniciar
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "BootReceiver: ${intent.action}")

        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // Iniciar el servicio de primer plano multimedia
                val serviceIntent = UnlockService.startIntent(context)
                ContextCompat.startForegroundService(context, serviceIntent)
                // Reprogramar alarmas existentes
                AlarmScheduler.schedule(context)
                // Programar alarmas de desbloqueo por día
                UnlockScheduler.schedule(context)
            }
            Intent.ACTION_USER_PRESENT -> {
                if (!UnlockService.isRunning) {
                    ContextCompat.startForegroundService(context, UnlockService.startIntent(context))
                }
            }
        }
    }
}
