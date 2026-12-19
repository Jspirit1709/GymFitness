package com.fitnnes.gym.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Recibe el disparo de la alarma (setAlarmClock o el fallback exacto).
 * Arranca el AlarmService en primer plano: sonido, vibración, cámara y la
 * notificación full-screen que abre AlarmActivity por encima del bloqueo.
 * Después rearma la próxima ocurrencia según los días configurados.
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_FIRE) return
        try {
            ContextCompat.startForegroundService(context, AlarmService.startIntent(context))
        } catch (e: Exception) {
            // En algunos equipos el FGS desde background se retrasa; la
            // notificación full-screen del servicio sigue siendo el camino.
            Log.e("AlarmReceiver", "No se pudo arrancar el servicio de alarma", e)
        }
        AlarmScheduler.schedule(context)
    }
}
